package dev.voltlog.s25

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

enum class Screen(private val words: Int) {
    BATTERY(R.string.app_name), LIVE(R.string.live_data), HEALTH(R.string.health_and_heat), SETTINGS(R.string.settings), HISTORY(R.string.history), USAGE(R.string.usage_today),
    DEBUG(R.string.debug_title), LINK(R.string.advanced), REMINDERS(R.string.alerts_title), ACCESS(R.string.background), ABOUT(R.string.about), RECOGNITION(R.string.detection), NAMES(R.string.charge_names), SKY(R.string.sky_title), BACKUP(R.string.backup_title), LANGUAGE(R.string.language_title), UPDATE(R.string.update_title), GUIDE(R.string.guide_title), FEEDBACK(R.string.feedback_title), THEME(R.string.theme_title), WIDGETS(R.string.widget_title);
    val title get() = tr(words)
}

// Distinct activities keep the platform's window and predictive back animations.
// No custom windowAnimationStyle, Activity override or always-on back interceptor.
class MainActivity : BatteryActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        openInLayers(opening)
        super.onCreate(savedInstanceState)
    }
}
class DetailsActivity : BatteryActivity()

open class BatteryActivity : ComponentActivity() {
    val app get() = application as VoltApp
    internal val opening = mutableFloatStateOf(OPENING_MS)
    var allowed by mutableStateOf(false)
    var unrestricted by mutableStateOf(false)
    var installs by mutableStateOf(false)
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshAccess() }
    private val askPlace = registerForActivityResult(ActivityResultContracts.RequestPermission()) { locateSkyNow() }
    private var askedAt = 0L
    private val askNear = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        app.devices.turn(ok)
        if (!ok) {
            Toast.makeText(this,tr(R.string.devices_refused),Toast.LENGTH_LONG).show()
            // An answer faster than a person means that the system no longer asks.
            if (android.os.SystemClock.elapsedRealtime()-askedAt < 400) appSettings()
        }
    }
    fun startDevices() {
        if (app.devices.allowed()) return app.devices.turn(true)
        askedAt = android.os.SystemClock.elapsedRealtime()
        askNear.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }
    private val askWidget = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val id = app.prefs.getInt("skyPending",-1)
        app.prefs.edit().remove("skyPending").apply()
        if (it.resultCode == RESULT_OK && id >= 0) followPhone(id) else {
            if (id >= 0) app.sky.phone.drop(id)
            if (!app.sky.state.value.on) locateSky()
        }
    }
    // The phone's own weather app first, where its widget can be used. Otherwise look it up.
    fun startSky() = if (app.sky.phone.available()) linkPhone() else locateSky()
    fun linkPhone() {
        val id = app.sky.phone.allocate()
        if (app.sky.phone.bind(id)) return followPhone(id)
        app.prefs.edit().putInt("skyPending",id).apply()
        runCatching { askWidget.launch(app.sky.phone.bindIntent(id)) }.onFailure {
            app.sky.phone.drop(id)
            if (!app.sky.state.value.on) locateSky()
        }
    }
    private fun followPhone(id: Int) {
        app.sky.link(id)
        lifecycleScope.launch { app.sky.refresh(true) }
    }
    // Automatic location first. Without it, the page where a city can be typed opens.
    fun locateSky() {
        app.sky.choose(null)
        if (app.sky.canLocate()) locateSkyNow() else askPlace.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    private fun locateSkyNow() {
        lifecycleScope.launch {
            app.sky.refresh(true)
            val t = app.sky.state.value.trouble
            if (this@BatteryActivity is MainActivity && (t == Trouble.PERMISSION || t == Trouble.LOCATION)) show(Screen.SKY)
        }
    }
    private fun refreshAccess() {
        allowed = getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        installs = packageManager.canRequestPackageInstalls()
        unrestricted = getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
    }
    fun notifications() {
        if (!allowed && !app.prefs.getBoolean("asked",false)) {
            app.prefs.edit().putBoolean("asked",true).apply()
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
    }
    fun optimize() {
        open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
    fun installSettings() = open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:$packageName")),
        Intent(Settings.ACTION_SECURITY_SETTINGS))
    fun browse(page: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(page))) }.onFailure {
            Toast.makeText(this,tr(R.string.no_browser),Toast.LENGTH_LONG).show()
        }
    }
    fun appSettings() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName")))
    fun batterySettings() = open(Intent(Intent.ACTION_POWER_USAGE_SUMMARY),Intent(Settings.ACTION_SETTINGS))
    private fun open(intent: Intent, fallback: Intent = Intent(Settings.ACTION_SETTINGS)) {
        runCatching { startActivity(intent) }.onFailure {
            runCatching { startActivity(fallback) }.onFailure {
                Toast.makeText(this,tr(R.string.open_by_hand),Toast.LENGTH_LONG).show()
            }
        }
    }
    override fun onResume() {
        super.onResume()
        refreshAccess()
        app.bridge.checkLink()
        app.updates.checkIfDue()
        app.devices.load()
        if (app.enabled) {
            app.syncRecovery()
            app.restoreRecorder()
        }
    }

    fun show(screen: Screen) {
        if (screen == Screen.USAGE && !app.bridge.state.value.ready) return batterySettings()
        if (screen == Screen.DEBUG && !app.prefs.getBoolean("developer", false)) return
        startActivity(Intent(this,DetailsActivity::class.java).putExtra("screen",screen.name))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        refreshAccess()
        val page = if (this is MainActivity) Screen.BATTERY
            else Screen.entries.firstOrNull { it.name == intent.getStringExtra("screen") } ?: Screen.SETTINGS
        setContent { VoltTheme { BatteryRoot(this,page) } }
    }
}

@Composable
internal fun BatteryRoot(host: BatteryActivity, page: Screen) {
    val app = host.app
    var intro by rememberSaveable { mutableStateOf(page == Screen.BATTERY && !app.prefs.getBoolean("intro",false)) }
    val error by app.issue.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalOpening provides if (page == Screen.BATTERY) host.opening else null) {
    Box(Modifier.fillMaxSize().background(Base).windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 620.dp).fillMaxSize()) {
            if (!intro) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val ink = White
                    if (page != Screen.BATTERY) IconButton(onClick = { host.finish() },modifier = Modifier.semantics { contentDescription = tr(R.string.back) }) {
                        Canvas(Modifier.size(24.dp).mirrored()) {
                            val p = Offset(7.dp.toPx(),center.y)
                            drawLine(ink,Offset(16.dp.toPx(),3.dp.toPx()),p,1.8.dp.toPx(),StrokeCap.Round)
                            drawLine(ink,p,Offset(16.dp.toPx(),21.dp.toPx()),1.8.dp.toPx(),StrokeCap.Round)
                        }
                    }
                    if (page == Screen.BATTERY) Logo(Modifier.padding(start = 9.dp,end = 6.dp).weight(1f).layered(at = 0f),31.sp)
                    else Text(page.title,Modifier.semantics { heading() }.padding(start = 3.dp).weight(1f),fontSize = 21.sp,fontWeight = FontWeight.Bold)
                    if (page == Screen.BATTERY) {
                        IconButton(onClick = { host.show(Screen.GUIDE) },modifier = Modifier.layered()) {
                            Icon(Bulb,tr(R.string.guide_title),Modifier.size(24.dp))
                        }
                        IconButton(onClick = { host.show(Screen.SETTINGS) },modifier = Modifier.layered()) {
                            Icon(Icons.Outlined.Settings,tr(R.string.settings),Modifier.size(24.dp))
                        }
                    }
                }
            }
            error?.let { Text(it,color = Amber,modifier = Modifier.padding(horizontal = 30.dp,vertical = 8.dp)) }
            if (intro) Intro(host) {
                app.prefs.edit().putBoolean("intro",true).apply()
                intro = false
                app.monitor(true)
                if (!host.allowed && !app.prefs.getBoolean("asked",false)) host.notifications()
            } else when (page) {
                Screen.BATTERY -> Home(host)
                Screen.HISTORY -> HistoryPage(app)
                Screen.HEALTH -> HealthPage(app,host::show)
                Screen.LIVE -> LivePage(app)
                Screen.USAGE -> UsagePage(host)
                Screen.LINK -> Page { Sheet { ShizukuPanel(app) } }
                Screen.DEBUG -> if (app.prefs.getBoolean("developer",false)) DebugPage(app) else About(host)
                Screen.SETTINGS -> Preferences(host)
                Screen.REMINDERS -> Reminders(host)
                Screen.ACCESS -> Page { AccessGuide(host); RecordingSummary(app) }
                Screen.ABOUT -> About(host)
                Screen.RECOGNITION -> RecognitionPage(app)
                Screen.NAMES -> NamesPage(app)
                Screen.SKY -> SkyPage(host)
                Screen.BACKUP -> BackupPage(app)
                Screen.LANGUAGE -> LanguagePage(app)
                Screen.THEME -> ThemePage(app)
                Screen.WIDGETS -> WidgetPage(host)
                Screen.UPDATE -> UpdatePage(host)
                Screen.GUIDE -> GuidePage(host)
                Screen.FEEDBACK -> FeedbackPage(host)
            }
        }
    }
    }
}
