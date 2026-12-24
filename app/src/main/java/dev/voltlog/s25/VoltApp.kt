package dev.voltlog.s25

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray

class VoltApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val prefs by lazy { getSharedPreferences("device", Context.MODE_PRIVATE) }
    internal val recordingHistory by lazy { RecordingHistory(prefs) }
    internal fun versionLabel() = packageManager.getPackageInfo(packageName,0).versionName ?: "—"
    val db by lazy { Room.databaseBuilder(this, LogDb::class.java, "voltlog.db")
        .addMigrations(LogDb.ADD_SIGNALS,LogDb.ADD_SCREEN).build() }
    val dao by lazy { db.dao() }
    private val currentDesign = MutableStateFlow(DesignCapacity())
    val design = currentDesign.asStateFlow()
    @OptIn(ExperimentalCoroutinesApi::class)
    val capacity by lazy {
        design.flatMapLatest { d ->
            dao.capacityCandidates(d.range.start,d.range.endInclusive)
                .map { CapacityStats(d,it) }
        }.combine(calibration.map { it.reference }.distinctUntilChanged()) { stats,ref ->
            stats.copy(reference=ref)
        }.stateIn(scope,SharingStarted.Eagerly,CapacityStats(design.value))
    }
    fun setDesign(mah: Int?) {
        val next = if (mah == null) readDesign(null) else DesignCapacity(mah,true)
        val editor = prefs.edit()
        if (mah == null) editor.remove("designMah") else editor.putInt("designMah",mah)
        editor.apply()
        currentDesign.value = next
    }
    internal val widgets by lazy { WidgetDesk(this,scope) }
    val backup by lazy { BackupDesk(this,scope) }
    val bridge by lazy { Bridge(this, scope) }
    val updates by lazy { UpdateDesk(this,scope) }
    val config = MutableStateFlow(Config())
    val live = MutableStateFlow<Live?>(null)
    val sky by lazy { WeatherDesk(this) { prefs } }
    val devices by lazy { DeviceDesk(this,{ widgets.devices() }) { prefs } }
    val running = MutableStateFlow(false)
    val issue = MutableStateFlow<String?>(null)
    val peak = MutableStateFlow<String?>(null)
    val calibration = MutableStateFlow(Calibration())
    internal val recorderStart = RecorderStart()
    internal val monitoring = MutableStateFlow(false)
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) {
            val edit = prefs.edit().putBoolean("enabled",value)
            if (!value && enabled) edit.putLong("recordingStopped",System.currentTimeMillis())
            edit.apply()
            monitoring.value = value
            if (!value) recorderStart.clear()
            syncRecovery()
            widgets.refresh()
        }
    override fun onCreate() {
        super.onCreate()
        Words.app = this
        loadSavedSettings()
        bridge.init()
        updates.load()
    }
    internal fun loadSavedSettings() {
        val p = prefs
        monitoring.value = enabled
        currentDesign.value = readDesign(p.getInt("designMah",0))
        val rules = runCatching {
            val data = JSONArray(p.getString("rules", "[]")!!)
            List(data.length()) {
                val r = data.getJSONArray(it)
                Rule(r.getString(0),r.getString(1),Mode.valueOf(r.getString(2)))
            }
        }.getOrDefault(emptyList())
        config.value = Config(p.getInt("limit",85),p.getInt("temp",42),
            p.getBoolean("full",true),p.getBoolean("hot",true),
            Scale.valueOf(p.getString("unit","AUTO")!!), Polarity.valueOf(p.getString("sign","AUTO")!!),rules,p.getBoolean("plug",true),p.getBoolean("lockBar",true))
        calibration.value = Calibration(Scale.valueOf(p.getString("detected","AUTO")!!),
            p.getInt("in",0),p.getInt("out",0),p.getBoolean("cross",false),
            Polarity.entries.firstOrNull { it.name == p.getString("counterDirection",null) } ?: Polarity.AUTO,
            factor=p.getInt("cellFactor",1), checks=p.getInt("checks",0),
            unit=CounterUnit.entries.firstOrNull { it.name == p.getString("counterUnit",null) } ?: CounterUnit.UNKNOWN,
            relative=p.getBoolean("relative",false),rejected=p.getBoolean("rejected",false),
            reference=p.getInt("reference",0).takeIf { it in designRange },
            grain=p.getLong("grain",0),observed=p.getLong("observed",0),
            voltage=VoltageUnit.entries.firstOrNull { it.name == p.getString("voltageUnit",null) } ?: VoltageUnit.UNKNOWN,
            moving=p.getBoolean("moving",false),withoutPower=p.getLong("withoutPower",0),
            counterActive=p.getBoolean("counterActive",false))
        BrandCharging.learned = loadNames(p)
        landscape.value = Landscape.entries.firstOrNull { it.name == p.getString("landscape",null) } ?: Landscape.LAKE
        sky.load()
        devices.load()
    }
    internal val landscape = MutableStateFlow(Landscape.LAKE)
    internal fun choose(l: Landscape) {
        landscape.value = l
        prefs.edit().putString("landscape",l.name).apply()
        widgets.refresh()
    }
    // Another language, or the tablet turned.
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        widgets.refresh()
    }
    fun configure(c: Config) {
        config.value = c
        val rules = JSONArray()
        c.rules.forEach { rules.put(JSONArray().put(it.key).put(it.value).put(it.mode.name)) }
        prefs.edit().putInt("limit",c.limit).putInt("temp",c.heat).putBoolean("full",c.fullAlert)
            .putBoolean("hot",c.hotAlert).putBoolean("plug",c.plugAlert).putBoolean("lockBar",c.lockBar).putString("unit",c.scale.name).putString("sign",c.direction.name)
            .putString("rules",rules.toString()).apply()
    }
    private fun loadNames(p: android.content.SharedPreferences) = runCatching {
        val data = org.json.JSONObject(p.getString("names","{}")!!)
        data.keys().asSequence().associateWith { k ->
            data.getJSONObject(k).let { Taught(cleanName(it.getString("name")),it.getLong("at")) }
        }
    }.getOrDefault(emptyMap())
    private fun saveNames(v: Map<String,Taught>) {
        BrandCharging.learned = v
        val data = org.json.JSONObject()
        v.forEach { (k,t) -> data.put(k,org.json.JSONObject().put("name",t.name).put("at",t.at)) }
        prefs.edit().putString("names",data.toString()).apply()
    }
    // An empty name remembers that the user does not want to be asked about this type.
    fun teach(key: String, name: String) =
        saveNames(BrandCharging.learned + (key to Taught(cleanName(name),System.currentTimeMillis())))
    // From an imported file. A name given on this phone stays.
    internal fun adoptNames(more: Map<String,Taught>) {
        val new = more.filter { (k,v) -> v.name.isNotEmpty() && k !in BrandCharging.learned }
        if (new.isNotEmpty()) saveNames(BrandCharging.learned + new)
    }
    fun forget(key: String) = saveNames(BrandCharging.learned - key)
    fun learn(v: Calibration) {
        if (v == calibration.value) return
        val previous = calibration.value
        calibration.value = v
        // Checkpoint observation time once per minute. Persist new conclusions immediately.
        if (v.observed > 0 && previous.observed/60000 == v.observed/60000 &&
            previous.withoutPower/60000 == v.withoutPower/60000 &&
            previous.copy(observed=v.observed,withoutPower=v.withoutPower) == v) return
        prefs.edit().putString("detected",v.inferred.name).putInt("in",v.into)
            .putInt("out",v.out).putBoolean("cross",v.counterChecked)
            .putString("counterDirection",v.counterDirection.name)
            .putInt("cellFactor",v.factor).putInt("checks",v.checks).putString("counterUnit",v.unit.name)
            .putBoolean("relative",v.relative).putBoolean("rejected",v.rejected)
            .putInt("reference",v.reference ?: 0).putLong("grain",v.grain).putLong("observed",v.observed)
            .putLong("withoutPower",v.withoutPower).putString("voltageUnit",v.voltage.name).putBoolean("moving",v.moving)
            .putBoolean("counterActive",v.counterActive).apply()
    }
    fun monitor(start: Boolean) {
        enabled = start
        issue.value = null
        if (start) restoreRecorder()
        else if (running.value) runCatching {
            startService(Intent(this,CollectorService::class.java).setAction(CollectorService.STOP))
        }.onFailure { stopService(Intent(this,CollectorService::class.java)) }
    }
}
