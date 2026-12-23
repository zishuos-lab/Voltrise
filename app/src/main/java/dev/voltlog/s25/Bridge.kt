package dev.voltlog.s25

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import rikka.shizuku.Shizuku

data class Dump(val at: Long, val session: Long, val text: String, val shellHealth: Int?) {
    val fields = Charger.fields(text)
    val soh = shellHealth?.takeIf { it in 1..110 } ?: Charger.dumpHealth(fields)
    val limit = Charger.dumpLimit(fields)
}
data class Link(val status: String = "未连接", val granted: Boolean = false, val ready: Boolean = false)
data class Ranking(val day: Daily? = null, val busy: Boolean = false, val error: String? = null)

class Bridge(private val app: Context, private val scope: CoroutineScope) {
    val state = MutableStateFlow(Link())
    val dump = MutableStateFlow<Dump?>(null)
    val ranking = MutableStateFlow(Ranking())
    val error = MutableStateFlow<String?>(null)
    private val pref = app.getSharedPreferences("usage", Context.MODE_PRIVATE)
    @Volatile private var remote: IReadings? = null
    @Volatile var currentSession: Long = 0
    private val rankingLock = Mutex()
    private val dumpLock = Mutex()
    @Volatile private var binding = false
    private var timeout: Job? = null
    @Volatile private var lastTry = -100000L
    private val args = Shizuku.UserServiceArgs(ComponentName(app, ShellReadings::class.java))
        .daemon(false).processNameSuffix("reader").tag("voltlog_readonly").version(1)
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (!allowed()) { clear("未连接或未授权"); return }
            if (binder == null || !binder.pingBinder()) { tryBackup(); return }
            binding = false
            timeout?.cancel()
            remote = IReadings.Stub.asInterface(binder)
            state.value = Link("已授权 · ADB", granted = true, ready = true)
            refreshDump()
            refreshUsage()
        }
        override fun onServiceDisconnected(name: ComponentName?) { clear("连接中断，点按重连") }
    }
    private fun tryBackup() {
        if (!binding || remote != null) return
        if (!allowed()) { clear("未连接或未授权"); return }
        binding = false
        remote = BinderReadings()
        state.value = Link("已授权 · Binder 备用方式",granted = true,ready = true)
        refreshDump()
        refreshUsage(force = true)
    }
    fun init() {
        Shizuku.addBinderDeadListener { clear("Shizuku 已停止") }
        Shizuku.addRequestPermissionResultListener { code, result ->
            if (code == 31) {
                if (result == PackageManager.PERMISSION_GRANTED) checkLink()
                else clear("未获授权，请在 Shizuku 中允许")
            }
        }
        Shizuku.addBinderReceivedListenerSticky { checkLink() }
    }
    private fun clear(label: String) {
        timeout?.cancel()
        binding = false
        remote = null
        dump.value = null
        ranking.value = Ranking()
        error.value = null
        state.value = Link(label)
    }
    private fun allowed() = runCatching {
        Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.getUid() == 2000 &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun checkLink(request: Boolean = false) {
        runCatching {
            when {
                !Shizuku.pingBinder() -> clear("请先启动 Shizuku")
                Shizuku.isPreV11() || Shizuku.getVersion() < 13 -> clear("请升级至 Shizuku 13 或更新版")
                Shizuku.getUid() != 2000 -> clear("只支持 ADB 模式")
                !allowed() -> {
                    clear("尚未授权")
                    if (request) {
                        if (Shizuku.shouldShowRequestPermissionRationale()) clear("请在 Shizuku 中手动允许")
                        else Shizuku.requestPermission(31)
                    }
                }
                (remote?.asBinder()?.pingBinder() != true || request && remote is BinderReadings) && (!binding || request) -> {
                    state.value = Link("正在连接…", granted = true)
                    binding = true
                    remote = null
                    timeout?.cancel()
                    timeout = scope.launch { delay(9000); tryBackup() }
                    runCatching { Shizuku.bindUserService(args, connection) }.onFailure { tryBackup() }
                }
            }
        }.onFailure { clear("连接失败，请重试") }
    }
    fun refreshDump(session: Long = currentSession) {
        val reader = remote ?: return
        if (!dumpLock.tryLock()) return
        scope.launch(Dispatchers.IO) {
            try {
                if (!allowed()) { clear("未连接或未授权"); return@launch }
                val text = reader.battery()
                val soh = runCatching { reader.stateOfHealth() }.getOrNull()
                if (reader === remote && session == currentSession) {
                    dump.value = Dump(System.currentTimeMillis(), session, text, soh?.takeUnless { it == Int.MIN_VALUE })
                    error.value = null
                }
            } catch (_: Exception) { error.value = "读取 dumpsys battery 失败，检查授权后重试" }
            finally { dumpLock.unlock() }
        }
    }

    private fun saved(): Daily? = runCatching {
        val o = JSONObject(pref.getString("day", "")!!)
        Daily(o.getLong("start"), o.getLong("end"), o.getLong("epoch"),
            o.getJSONArray("last").drains(), o.getJSONArray("total").drains(),
            o.getInt("resets"), o.getString("day"))
    }.getOrNull()
    private fun save(d: Daily) {
        val o = JSONObject().put("start", d.start).put("end", d.end).put("epoch", d.epoch)
            .put("last",d.last.toJson()).put("total",d.totals.toJson())
            .put("resets",d.resets).put("day",d.day)
        pref.edit().putString("day",o.toString()).apply()
    }
    fun refreshUsage(force: Boolean = false) {
        val reader = remote ?: return
        val clock = SystemClock.elapsedRealtime()
        val current = ranking.value.day
        if (!force && clock - lastTry < 60_000) return
        val wall = System.currentTimeMillis()
        if (!force && current != null && wall - current.end in 0L..899999L &&
            current.day == Daily.dayOf(wall)) { lastTry = clock; return }
        if (!rankingLock.tryLock()) return
        lastTry = clock
        scope.launch(Dispatchers.IO) {
            try {
                if (!allowed()) { clear("未连接或未授权"); return@launch }
                val now = System.currentTimeMillis()
                val previous = saved()?.takeIf { it.day == Daily.dayOf(now) }
                if (!force && previous != null && now - previous.end in 0L..899999L) {
                    if (reader === remote) ranking.value = Ranking(previous)
                    return@launch
                }
                ranking.value = Ranking(previous, busy = true)
                val o = JSONObject(reader.usage())
                if (o.has("error")) throw IllegalStateException(o.getString("error"))
                val snapshot = Counters(o.getLong("epoch"), o.getJSONArray("apps").drains())
                val day = Daily.add(previous, snapshot, System.currentTimeMillis())
                if (reader === remote && allowed()) {
                    save(day)
                    ranking.value = Ranking(day)
                }
            } catch (e: Exception) {
                if (reader === remote) ranking.value = ranking.value.copy(busy = false,
                    error = "无法读取应用耗电。${e.message.orEmpty().take(90)}")
            } finally { rankingLock.unlock() }
        }
    }
}
