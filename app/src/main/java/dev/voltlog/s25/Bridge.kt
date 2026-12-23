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
data class Link(val status: Int = R.string.link_none, val granted: Boolean = false, val ready: Boolean = false)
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
            if (!allowed()) { clear(R.string.link_missing); return }
            if (binder == null || !binder.pingBinder()) { tryBackup(); return }
            binding = false
            timeout?.cancel()
            remote = IReadings.Stub.asInterface(binder)
            state.value = Link(R.string.link_adb, granted = true, ready = true)
            refreshDump()
            refreshUsage()
        }
        override fun onServiceDisconnected(name: ComponentName?) { clear(R.string.link_lost) }
    }
    private fun tryBackup() {
        if (!binding || remote != null) return
        if (!allowed()) { clear(R.string.link_missing); return }
        binding = false
        remote = BinderReadings()
        state.value = Link(R.string.link_binder,granted = true,ready = true)
        refreshDump()
        refreshUsage(force = true)
    }
    fun init() {
        Shizuku.addBinderDeadListener { clear(R.string.link_stopped) }
        Shizuku.addRequestPermissionResultListener { code, result ->
            if (code == 31) {
                if (result == PackageManager.PERMISSION_GRANTED) checkLink()
                else clear(R.string.link_refused)
            }
        }
        Shizuku.addBinderReceivedListenerSticky { checkLink() }
    }
    private fun clear(label: Int) {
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
                !Shizuku.pingBinder() -> clear(R.string.link_start)
                Shizuku.isPreV11() || Shizuku.getVersion() < 13 -> clear(R.string.link_update)
                Shizuku.getUid() != 2000 -> clear(R.string.link_adb_only)
                !allowed() -> {
                    clear(R.string.link_unasked)
                    if (request) {
                        if (Shizuku.shouldShowRequestPermissionRationale()) clear(R.string.link_by_hand)
                        else Shizuku.requestPermission(31)
                    }
                }
                (remote?.asBinder()?.pingBinder() != true || request && remote is BinderReadings) && (!binding || request) -> {
                    state.value = Link(R.string.link_busy, granted = true)
                    binding = true
                    remote = null
                    timeout?.cancel()
                    timeout = scope.launch { delay(9000); tryBackup() }
                    runCatching { Shizuku.bindUserService(args, connection) }.onFailure { tryBackup() }
                }
            }
        }.onFailure { clear(R.string.link_failed) }
    }
    fun refreshDump(session: Long = currentSession) {
        val reader = remote ?: return
        if (!dumpLock.tryLock()) return
        scope.launch(Dispatchers.IO) {
            try {
                if (!allowed()) { clear(R.string.link_missing); return@launch }
                val text = reader.battery()
                val soh = runCatching { reader.stateOfHealth() }.getOrNull()
                if (reader === remote && session == currentSession) {
                    dump.value = Dump(System.currentTimeMillis(), session, text, soh?.takeUnless { it == Int.MIN_VALUE })
                    error.value = null
                }
            } catch (_: Exception) { error.value = tr(R.string.dump_failed) }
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
                if (!allowed()) { clear(R.string.link_missing); return@launch }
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
                    error = e.message.orEmpty().take(90))
            } finally { rankingLock.unlock() }
        }
    }
}
